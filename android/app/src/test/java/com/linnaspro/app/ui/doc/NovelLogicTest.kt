package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocChapterData
import com.linnaspro.app.DocReadData
import com.linnaspro.app.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelLogicTest {

    private fun docOf(vararg chapters: DocChapterData): DocReadData = DocReadData(
        name = "book.txt",
        format = "TXT",
        size = 1,
        modTime = 1,
        supported = true,
        reason = "",
        text = "",
        chapters = chapters.toList(),
        words = 0,
    )

    @Test
    fun readerChaptersFiltersVolumesAndKeepsSourceIndexAndVolumeContext() {
        val doc = docOf(
            DocChapterData("第一卷 家有妖狐", "", level = 1, kind = "volume"),
            DocChapterData("第一章 家有狐妖", "正文一\n\n正文二", kind = "chapter", volume = "第一卷 家有妖狐"),
            DocChapterData("第二章 绝色佳人", "正文三", kind = "chapter", volume = "第一卷 家有妖狐"),
            DocChapterData("空章", "  ", kind = "chapter"),
            DocChapterData("第二卷 吾师吾道", "", level = 1, kind = "volume"),
            DocChapterData("第六十章 前往中土", "正文四", kind = "chapter", volume = "第二卷 吾师吾道"),
        )
        val list = NovelLogic.readerChapters(doc)
        assertEquals(3, list.size)
        assertEquals(1, list[0].sourceIndex)
        assertEquals("第一卷 家有妖狐", list[0].volume)
        assertEquals("第一卷 家有妖狐", list[1].volume)
        assertEquals("第二卷 吾师吾道", list[2].volume)
        assertEquals(5, list[2].sourceIndex)
        assertEquals("第一章 家有狐妖", list[0].title)

        val toc = NovelLogic.tocRows(list)
        // 同卷只出现一次卷标题,卷下按顺序挂章节。
        assertEquals(5, toc.size)
        assertTrue(toc[0] is TocRow.Volume)
        assertTrue(toc[1] is TocRow.Chapter)
        assertTrue(toc[2] is TocRow.Chapter)
        assertTrue(toc[3] is TocRow.Volume)
        assertTrue(toc[4] is TocRow.Chapter)
        assertEquals(2, (toc[4] as TocRow.Chapter).chapterIndex)
    }

    @Test
    fun tocRowsSupportsSearchAndReverseWithVolumeHeaders() {
        val list = listOf(
            ReaderChapter(0, "第一章 家有狐妖", "正文一", volume = "第一卷 家有妖狐"),
            ReaderChapter(1, "第二章 绝色佳人", "正文二", volume = "第一卷 家有妖狐"),
            ReaderChapter(2, "第六十章 前往中土", "正文三", volume = "第二卷 吾师吾道"),
            ReaderChapter(3, "第六十一章 中土风云", "正文四", volume = "第二卷 吾师吾道"),
        )
        // 倒序：卷分组与组内章节都反转，卷标题仍在组首。
        val desc = NovelLogic.tocRows(list, desc = true)
        assertEquals(
            listOf("第二卷 吾师吾道", "第六十一章 中土风云", "第六十章 前往中土", "第一卷 家有妖狐", "第二章 绝色佳人", "第一章 家有狐妖"),
            desc.map { row ->
                when (row) {
                    is TocRow.Volume -> row.title
                    is TocRow.Chapter -> row.title
                }
            },
        )
        assertEquals(3, (desc[1] as TocRow.Chapter).chapterIndex)
        assertEquals(4, NovelLogic.tocChapterCount(desc))

        // 按章名匹配保留所属卷标题。
        val byTitle = NovelLogic.tocRows(list, query = "中土")
        assertEquals("第二卷 吾师吾道", (byTitle[0] as TocRow.Volume).title)
        assertEquals(2, NovelLogic.tocChapterCount(byTitle))

        // 按卷名匹配保留该卷全部章节。
        val byVolume = NovelLogic.tocRows(list, query = "家有妖狐")
        assertEquals(3, byVolume.size)
        assertEquals(2, NovelLogic.tocChapterCount(byVolume))

        // 搜索 + 倒序叠加，空结果返回空列表。
        val combined = NovelLogic.tocRows(list, query = "中土", desc = true)
        assertEquals("第六十一章 中土风云", (combined[1] as TocRow.Chapter).title)
        assertTrue(NovelLogic.tocRows(list, query = "不存在的章节").isEmpty())
    }

    @Test
    fun readerChaptersWithVolumeOnlyAndBlankBodyFallsBackEmpty() {
        val doc = docOf(DocChapterData("第一卷", "", kind = "volume"))
        assertTrue(NovelLogic.readerChapters(doc).isEmpty())
    }

    @Test
    fun longChapterSplitPreservesVolumeMetadata() {
        val big = "x".repeat(DocPager.MAX_CHAPTER_CHARS + 500)
        val doc = docOf(
            DocChapterData("第一卷", "", level = 1, kind = "volume"),
            DocChapterData("第一章", big, kind = "chapter", volume = "第一卷"),
        )
        val list = NovelLogic.readerChapters(doc)
        assertEquals(2, list.size)
        assertTrue(list.all { it.volume == "第一卷" })
        assertEquals(1, list[0].sourceIndex)
        assertEquals(2, list[1].sourceIndex)
    }

    @Test
    fun progressPercentAndPagePercent() {
        assertEquals(0, NovelLogic.progressPercent(0, 4, 0, 10))
        assertEquals(50, NovelLogic.progressPercent(1, 4, 0, 1))
        assertEquals(100, NovelLogic.progressPercent(3, 4, 9, 10))
        assertEquals(0, NovelLogic.progressPercent(0, 0, 0, 0))
        assertEquals(100, NovelLogic.pagePercent(0, 1))
        assertEquals(50, NovelLogic.pagePercent(1, 4))
        assertEquals(100, NovelLogic.pagePercent(3, 4))
    }

    @Test
    fun pageForChapterAndParaAtPageStartRoundTrip() {
        val pages = listOf(
            DocPageData("第一章", "book", "a\n\nb", 1, chapterIndex = 1),
            DocPageData("第一章", "book", "c\n\nd\n\ne", 2, chapterIndex = 1),
            DocPageData("第二章", "book", "f\n\ng", 3, chapterIndex = 2),
        )
        assertEquals(0, NovelLogic.pageForChapter(pages, 1, 0))
        assertEquals(0, NovelLogic.pageForChapter(pages, 1, 1))
        assertEquals(1, NovelLogic.pageForChapter(pages, 1, 2))
        assertEquals(1, NovelLogic.pageForChapter(pages, 1, 4))
        assertEquals(2, NovelLogic.pageForChapter(pages, 2, 0))
        assertEquals(0, NovelLogic.paraAtPageStart(pages, 0))
        assertEquals(2, NovelLogic.paraAtPageStart(pages, 1))
        val next = listOf(
            DocPageData("第一卷", "book", "h", 1, chapterIndex = 0),
            DocPageData("第二章", "book", "i", 2, chapterIndex = 2),
        )
        assertEquals(0, NovelLogic.paraAtPageStart(next, 1))
        assertEquals(0, NovelLogic.paraAtPageStart(next, 0))
    }

    @Test
    fun searchChapterAndBookLimitAndLocateParagraph() {
        val chapterText = "第一节 开头。\n\n这里提到月光，很美的月光。\n\n结尾"
        val chapter = NovelLogic.searchChapter(chapterText, "月光", 2, "第一章")
        assertEquals(2, chapter.size)
        assertEquals(1, chapter[0].paraIndex)
        assertEquals(1, chapter[1].paraIndex)
        assertTrue(chapter[0].snippet.contains("月光"))

        val doc = docOf(
            DocChapterData("第一卷", "", kind = "volume"),
            DocChapterData("第一章", "a\n\nb 月光", kind = "chapter", volume = "第一卷"),
            DocChapterData("第二章", "月光 月光", kind = "chapter", volume = "第一卷"),
        )
        val chapters = NovelLogic.readerChapters(doc)
        val hits = NovelLogic.searchBook(chapters, "月光")
        assertEquals(3, hits.size)
        assertEquals(0, hits[0].chapterIndex)
        assertEquals(1, hits[0].paraIndex)
        assertEquals(1, hits[2].chapterIndex)
        assertEquals("第二章", hits[2].chapterTitle)

        val capped = NovelLogic.searchBook(chapters, "月光", limit = 2)
        assertEquals(2, capped.size)
        assertTrue(NovelLogic.searchBook(chapters, "   ").isEmpty())
    }

    @Test
    fun paragraphsForSecondsAndChineseDetection() {
        val ps = listOf("1234567890", "1234567890", "1234567890")
        assertEquals(3, NovelLogic.paragraphsForSeconds(ps, 0, 0.6f, 15))
        assertTrue(NovelLogic.paragraphsForSeconds(ps, 0, 2.4f, 15) >= 1)
        assertTrue(NovelLogic.containsCjk("abc中文"))
        assertFalse(NovelLogic.containsCjk("hello 123"))
    }

    @Test
    fun seekInChapterUsesActualCharOffsetAndClampsAtChapterBounds() {
        val ps = listOf("a".repeat(100), "b".repeat(100), "c".repeat(100))
        // 0.6 语速 × 15 秒 = 45 字。
        assertEquals(0 to 45, NovelLogic.seekInChapter(ps, 0, 0, 15, 0.6f))
        assertEquals(0 to 65, NovelLogic.seekInChapter(ps, 1, 10, -15, 0.6f))
        assertEquals(1 to 20, NovelLogic.seekInChapter(ps, 0, 75, 15, 0.6f))
        // 越界时夹在章节首尾,由调用方决定是否翻章。
        assertEquals(2 to 100, NovelLogic.seekInChapter(ps, 2, 90, 15, 0.6f))
        assertEquals(0 to 0, NovelLogic.seekInChapter(ps, 0, 10, -15, 0.6f))
        assertNull(NovelLogic.seekInChapter(emptyList(), 0, 0, 15, 1f))
        assertNull(NovelLogic.seekInChapter(ps, 0, 0, 0, 1f))
    }

    @Test
    fun docPageCacheReusesResultAndInvalidatesOnModTimeChange() {
        val doc = docOf(
            DocChapterData("第一章", "第一段\n\n第二段"),
            DocChapterData("第二章", "第三段"),
        )
        val key = DocPageCache.keyOf("/lib1/doc/a.txt", doc)
        DocPageCache.clear()
        var calls = 0
        val first = DocPageCache.getOrBuild(key) {
            calls++
            val ch = NovelLogic.readerChapters(doc)
            val pg = DocPager.pages(doc)
            DocPagedDoc(ch, pg, IntArray(pg.size))
        }
        val second = DocPageCache.getOrBuild(key) {
            calls++
            DocPagedDoc(emptyList(), emptyList(), IntArray(0))
        }
        assertSame(first, second)
        assertEquals(1, calls)
        assertEquals(2, first.pages.size)
        // 文件修改时间 / 大小变化后缓存键失效。
        assertTrue(DocPageCache.keyOf("/lib1/doc/a.txt", doc.copy(modTime = 2)) != key)
        assertTrue(DocPageCache.keyOf("/lib1/doc/a.txt", doc.copy(size = 2)) != key)
        DocPageCache.clear()
        assertNull(DocPageCache.get(key))
    }

    @Test
    fun streakAndWeekStats() {
        val today = "2026-12-24"
        assertEquals(0, NovelLogic.streakDays(emptySet(), today))
        assertEquals(0, NovelLogic.streakDays(setOf("2026-12-22"), today))
        assertEquals(1, NovelLogic.streakDays(setOf("2026-12-23"), today))
        assertEquals(3, NovelLogic.streakDays(setOf("2026-12-22", "2026-12-23", "2026-12-24"), today))
        val map = mapOf(
            "2026-12-24" to 60L,
            "2026-12-23" to 120L,
            "2026-12-17" to 30L,
            "2026-12-16" to 999L,
        )
        // 只统计最近 7 天:12-18..12-24;12-17 与 12-16 不计入。
        assertEquals(180L, NovelLogic.weekSeconds(map, today))
        assertEquals("2026-12-23", NovelLogic.shiftDay(today, -1))
        assertNull(NovelLogic.shiftDay("not-a-day", -1))
    }

    private fun entry(name: String, size: Long = 10, mod: Long = 1) =
        Entry(name = name, isDir = false, size = size, modTime = mod, vpath = "/lib1/doc/$name")

    @Test
    fun booksAndVisibleBooksFiltersSortsAndContinue() {
        val e1 = entry("Alpha.txt", mod = 100)
        val e2 = entry("Beta.txt", mod = 200)
        val e3 = entry("Gamma.txt", mod = 300)
        val entries = listOf(e1, e2, e3)
        val metas = mapOf(
            e1.vpath!! to NovelBookMeta(chapter = 2, para = 5, pct = 40, chapterTitle = "C2", at = 500, words = 1000, chapterCount = 10),
            e2.vpath!! to NovelBookMeta(chapter = 0, para = 0, pct = 100, at = 400, words = 2000, chapterCount = 5),
        )
        val lists = listOf(DocBookList("l1", "L", items = listOf(DocSaved(e1.vpath!!, e1.name, 5, 40, 10, 100))))
        val books = NovelLogic.books(
            entries = entries,
            metas = metas,
            legacyProgress = mapOf(e3.vpath!! to NovelProgress(page = 1, pct = 10, at = 300)),
            removed = emptySet(),
            pinned = setOf(e3.vpath!!),
            finished = emptySet(),
            bookmarked = setOf(e2.vpath!!),
            booklists = lists,
        )
        assertEquals(3, books.size)
        // 置顶的书排最前。
        assertEquals("Gamma.txt", books[0].fileName)
        assertTrue(books.first { it.vpath == e1.vpath }.booklistIds.contains("l1"))
        assertTrue(books.first { it.vpath == e2.vpath }.done)
        assertEquals("Alpha", NovelLogic.titleOf("Alpha.txt"))

        val onlyRecent = NovelLogic.visibleBooks(books, "", ShelfFilter.Recent, ShelfSort.Recent)
        assertTrue(onlyRecent.none { it.vpath == e2.vpath && !it.hasProgress })
        assertEquals(3, onlyRecent.size)
        val marked = NovelLogic.visibleBooks(books, "", ShelfFilter.Bookmarked, ShelfSort.Name)
        assertEquals(listOf("Beta.txt"), marked.map { it.fileName })
        val finished = NovelLogic.visibleBooks(books, "", ShelfFilter.Finished, ShelfSort.Name)
        assertEquals(listOf("Beta.txt"), finished.map { it.fileName })
        val serial = NovelLogic.visibleBooks(books, "", ShelfFilter.Serial, ShelfSort.Name)
        assertEquals(2, serial.size)
        assertEquals(listOf("Alpha.txt", "Beta.txt", "Gamma.txt").sorted(), NovelLogic.visibleBooks(books, "", ShelfFilter.All, ShelfSort.Name).map { it.fileName }.sorted())
        val search = NovelLogic.visibleBooks(books, "alp", ShelfFilter.All, ShelfSort.Recent)
        assertEquals(listOf("Alpha.txt"), search.map { it.fileName })
        val restricted = NovelLogic.visibleBooks(books, "", ShelfFilter.All, ShelfSort.Recent, setOf(e2.vpath!!))
        assertEquals(listOf("Beta.txt"), restricted.map { it.fileName })

        // 继续阅读优先最近在读且未读完的一本。
        assertEquals(e1.vpath, NovelLogic.continueBook(books)?.vpath)
        // 移出书架后不再出现。
        val hidden = NovelLogic.books(entries, metas, emptyMap(), setOf(e1.vpath!!), emptySet(), emptySet(), emptySet(), emptyList())
        assertEquals(2, hidden.size)
    }

    @Test
    fun resetProgressIgnoresLegacyTimestampAndAddedSortUsesModTime() {
        val a = entry("Old.txt", mod = 100)
        val b = entry("New.txt", mod = 300)
        val entries = listOf(a, b)
        // 重置后的 meta:at 归零;旧版 progress 映射里还留着更晚的时间戳,不能把书顶回继续阅读。
        val metas = mapOf(
            a.vpath!! to NovelBookMeta(chapter = 0, para = 0, pct = 0, at = 0, words = 100, chapterCount = 3),
            b.vpath!! to NovelBookMeta(chapter = 2, para = 1, pct = 30, at = 50, words = 200, chapterCount = 5),
        )
        val legacy = mapOf(a.vpath!! to NovelProgress(page = 0, pct = 60, at = 9999))
        val books = NovelLogic.books(entries, metas, legacy, emptySet(), emptySet(), emptySet(), emptySet(), emptyList())
        val bookA = books.first { it.vpath == a.vpath }
        assertEquals(0, bookA.pct)
        assertEquals(0L, bookA.lastReadAt)
        assertFalse(bookA.hasProgress)
        assertEquals(b.vpath, NovelLogic.continueBook(books)?.vpath)

        // 没有任何 meta 的旧数据仍能回退读取 legacy。
        val onlyLegacy = NovelLogic.books(
            listOf(a), emptyMap(), mapOf(a.vpath!! to NovelProgress(page = 3, pct = 42, at = 888)),
            emptySet(), emptySet(), emptySet(), emptySet(), emptyList(),
        ).single()
        assertEquals(42, onlyLegacy.pct)
        assertEquals(888L, onlyLegacy.lastReadAt)

        // “最近加入”按入库时间排序,不随阅读时间漂移。
        val added = NovelLogic.visibleBooks(books, "", ShelfFilter.All, ShelfSort.Added)
        assertEquals(listOf("New.txt", "Old.txt"), added.map { it.fileName })
        assertEquals(100L, bookA.addedAt)
    }

    @Test
    fun bookmarkSnippetAtClampsIndexes() {
        val chapters = listOf(ReaderChapter(0, "第一章", "第一段\n\n第二段很长很长", "第一卷"))
        assertEquals("第二段很长", NovelLogic.snippetAt(chapters, 0, 1, maxLen = 5))
        assertEquals("第一段", NovelLogic.snippetAt(chapters, 0, -3, maxLen = 5))
        assertEquals("", NovelLogic.snippetAt(emptyList(), 0, 0))
    }

    @Test
    fun resolvePositionHandlesModeSwitchAndLegacyData() {
        val chapters = listOf(
            ReaderChapter(0, "第一章", "a\n\nb\n\nc", ""),
            ReaderChapter(1, "第二章", "d\n\ne", ""),
        )
        val pages = listOf(
            DocPageData("第一章", "book", "a\n\nb", 1, chapterIndex = 0),
            DocPageData("第一章", "book", "c", 2, chapterIndex = 0),
            DocPageData("第二章", "book", "d\n\ne", 3, chapterIndex = 1),
        )
        val starts = intArrayOf(0, 2, 0)
        val map = mapOf(0 to 0, 1 to 1)

        // 滚动模式存的段落下标 → 切到分页后落到包含该段落的页。
        val toPaged = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 1, savedPara = 1, savedMode = NovelReadMode.Scroll.name, targetPaged = true,
        )
        assertEquals(NovelPosition(1, 1, 2), toPaged)

        // 分页模式存的页号 → 切回滚动后换算成该页起始段落,不会把页号当段落下标。
        val toScroll = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 2, savedMode = NovelReadMode.Vertical.name, targetPaged = false,
        )
        assertEquals(NovelPosition(1, 0, 2), toScroll)

        // 分页进度里保存的章节是旧值(切页前)时,以页所属章节为准。
        val pagedStay = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 1, savedMode = NovelReadMode.Horizontal.name, targetPaged = true,
        )
        assertEquals(NovelPosition(0, 2, 1), pagedStay)

        // 旧版空白模式:分页时按页号兼容,滚动时按段落下标兼容。
        val legacyPaged = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 1, savedMode = "", targetPaged = true,
        )
        assertEquals(NovelPosition(0, 2, 1), legacyPaged)
        val legacyScroll = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 1, savedMode = "", targetPaged = false,
        )
        assertEquals(NovelPosition(0, 1, 0), legacyScroll)

        // 越界与空章节兜底。
        assertEquals(NovelPosition(0, 0, 0), NovelLogic.resolvePosition(
            emptyList(), pages, starts, map, 9, 99, NovelReadMode.Scroll.name, true,
        ))
    }

    @Test
    fun pctProgressFromWebRestoresPageAndPercentBoundaries() {
        val chapters = listOf(
            ReaderChapter(0, "第一章", "a\n\nb\n\nc", ""),
            ReaderChapter(1, "第二章", "d\n\ne", ""),
        )
        val pages = listOf(
            DocPageData("第一章", "book", "a\n\nb", 1, chapterIndex = 0),
            DocPageData("第一章", "book", "c", 2, chapterIndex = 0),
            DocPageData("第二章", "book", "d\n\ne", 3, chapterIndex = 1),
        )
        val starts = intArrayOf(0, 2, 0)
        val map = mapOf(0 to 0, 1 to 1)

        assertEquals(0, NovelLogic.pageForPercent(emptyList(), 50))
        assertEquals(0, NovelLogic.pageForPercent(pages.take(1), 80))
        assertEquals(0, NovelLogic.pageForPercent(pages, 0))
        assertEquals(2, NovelLogic.pageForPercent(pages, 100))
        assertEquals(1, NovelLogic.pageForPercent(pages, 50))
        assertEquals(2, NovelLogic.pageForPercent(pages, 130))

        // Web 同步来的百分比:50% → 第 2 页(下标 1,第一章第二段起),章节与段落下标以该页为准。
        val mid = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 0, savedMode = "Pct", targetPaged = true, savedPct = 50,
        )
        assertEquals(NovelPosition(0, 2, 1), mid)
        val end = NovelLogic.resolvePosition(
            chapters, pages, starts, map,
            savedChapter = 0, savedPara = 0, savedMode = "Pct", targetPaged = false, savedPct = 100,
        )
        assertEquals(NovelPosition(1, 0, 2), end)
        // 未分页 / 空页时 Pct 退化到常规路径,不越界。
        val noPages = NovelLogic.resolvePosition(
            chapters, emptyList(), starts, map,
            savedChapter = 1, savedPara = 0, savedMode = "Pct", targetPaged = false, savedPct = 80,
        )
        assertEquals(NovelPosition(1, 0, 0), noPages)
    }

    @Test
    fun bookmarkChapterIndexPrefersIndexAndFallsBackToTitle() {
        val chapters = listOf(
            ReaderChapter(0, "第一章", "a", ""),
            ReaderChapter(1, "重复章", "b", ""),
            ReaderChapter(2, "重复章", "c", ""),
        )
        fun bm(chapter: String, ci: Int) = NovelBookmark("id", "/b", "book", chapter, "", 0, 0, 0, ci)
        assertEquals(2, NovelLogic.bookmarkChapterIndex(chapters, bm("重复章", 2)))
        // 下标对应的标题已被重新解析改掉 → 退回按标题找第一个。
        assertEquals(1, NovelLogic.bookmarkChapterIndex(chapters, bm("重复章", 0)))
        assertEquals(0, NovelLogic.bookmarkChapterIndex(chapters, bm("第一章", -1)))
        assertEquals(0, NovelLogic.bookmarkChapterIndex(chapters, bm("", -1)))
    }

    @Test
    fun shelfColumnsScalesForFoldableAndTabletWidths() {
        // 手机竖屏 / 横屏保持 3 列,折叠屏展开态与平板逐级增加列数。
        assertEquals(3, NovelLogic.shelfColumns(360))
        assertEquals(3, NovelLogic.shelfColumns(640))
        assertEquals(4, NovelLogic.shelfColumns(720))
        assertEquals(5, NovelLogic.shelfColumns(900))
        assertEquals(6, NovelLogic.shelfColumns(1200))
        assertEquals(6, NovelLogic.shelfColumns(1600))
        // 列数单调不减。
        var prev = 0
        for (w in 320..1600 step 40) {
            val c = NovelLogic.shelfColumns(w)
            assertTrue(c >= prev)
            assertTrue(c in 3..6)
            prev = c
        }
    }

    @Test
    fun autoDoublePageOnlyForTabletLandscapeOrExplicitPreference() {
        // 手机(含横屏)不强制双页,尊重用户设置。
        assertFalse(NovelLogic.autoDoublePage(isTablet = false, landscape = true, preferDouble = false))
        assertTrue(NovelLogic.autoDoublePage(isTablet = false, landscape = false, preferDouble = true))
        // 平板竖屏不强制,横屏自动双页。
        assertFalse(NovelLogic.autoDoublePage(isTablet = true, landscape = false, preferDouble = false))
        assertTrue(NovelLogic.autoDoublePage(isTablet = true, landscape = true, preferDouble = false))
        assertTrue(NovelLogic.autoDoublePage(isTablet = true, landscape = false, preferDouble = true))
        // 宽屏布局常量:抽屉比正文页略窄,均小于常见平板宽度。
        assertTrue(NovelLogic.NOVEL_DRAWER_MAX_WIDTH_DP in 480..720)
        assertTrue(NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP in 600..840)
        assertTrue(NovelLogic.NOVEL_DRAWER_MAX_WIDTH_DP <= NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP)
    }
}