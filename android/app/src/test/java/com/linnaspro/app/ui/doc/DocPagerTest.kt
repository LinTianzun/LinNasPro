package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocChapterData
import com.linnaspro.app.DocReadData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 文档阅读器纯逻辑单测:章节兜底、分页、搜索计数、对话段落与进度。 */
class DocPagerTest {
    private fun doc(text: String, chapters: List<DocChapterData> = emptyList()) = DocReadData(
        name = "demo.md", format = "MD", size = 123, modTime = 1, supported = true,
        reason = "", text = text, chapters = chapters, words = 0,
    )

    @Test
    fun `无 chapters 时整篇作为一章并以文件名作标题`() {
        val chs = DocPager.chapters(doc("hello"))
        assertEquals(1, chs.size)
        assertEquals("demo", chs[0].title)
    }

    @Test
    fun `空文档没有页`() {
        assertTrue(DocPager.pages(doc("   \n  ")).isEmpty())
    }

    @Test
    fun `按段落边界分页且页码连续`() {
        val para = "段落内容".repeat(80) // 320 字
        val text = List(12) { para }.joinToString("\n\n")
        val pages = DocPager.pages(doc(text))
        assertTrue(pages.size >= 2)
        assertEquals((1..pages.size).toList(), pages.map { it.page })
        // 不在段落中间切:每页文本都是完整段落的拼接
        pages.forEach { p ->
            DocPager.paragraphs(p.text).forEach { assertTrue(para.contains(it)) }
        }
    }

    @Test
    fun `epub 多章各自成页且保留章节名`() {
        val d = doc("", listOf(DocChapterData("第一章", "甲\n乙"), DocChapterData("第二章", "丙")))
        val pages = DocPager.pages(d)
        assertEquals(2, pages.size)
        assertEquals("第一章", pages[0].chapter)
        assertEquals("第二章", pages[1].chapter)
    }

    @Test
    fun `搜索计数大小写不敏感且重叠不重复计`() {
        assertEquals(2, DocPager.countMatches("MediaHide mediahide", "MEDIAHIDE"))
        assertEquals(0, DocPager.countMatches("abc", "  "))
        assertEquals(1, DocPager.countMatches("aaa", "aa"))
    }

    @Test
    fun `引号开头视为对话段落`() {
        assertTrue(DocPager.isDialog("“你好”"))
        assertTrue(DocPager.isDialog("「你好」"))
        assertFalse(DocPager.isDialog("普通叙述"))
    }

    @Test
    fun `进度按当前页与总页数取整并夹在 0 到 100`() {
        assertEquals(50, DocPager.progress(0, 2))
        assertEquals(100, DocPager.progress(9, 10))
        assertEquals(0, DocPager.progress(0, 0))
    }

    @Test
    fun `chapters 带卷章层级并按章节下标映射页码`() {
        val d = doc(
            "",
            listOf(
                DocChapterData("第一卷 风起", "", level = 1),
                DocChapterData("第一章 初见", "正文一"),
                DocChapterData("第二章 重逢", "正文二"),
            ),
        )
        val pages = DocPager.pages(d)
        assertEquals(listOf(1, 2), pages.map { it.chapterIndex })
        val starts = DocPager.chapterStarts(pages, 3)
        assertEquals(listOf(0, 0, 1), starts.toList())
    }

    @Test
    fun `大章节客户端兜底拆分且不丢正文`() {
        val big = "段落内容".repeat(8000) // 32k chars > 24000
        val d = doc("", listOf(DocChapterData("第一章", big, level = 2)))
        val chs = DocPager.chapters(d)
        assertTrue(chs.size >= 2)
        assertEquals("第一章", chs[0].title)
        assertEquals(big.length, chs.sumOf { it.text.length })
        chs.drop(1).forEach { assertTrue(it.title.contains(" · ")) }
    }

    @Test
    fun `按章累计全文命中数`() {
        val d = doc("fallback", listOf(DocChapterData("a", "MediaHide x"), DocChapterData("b", "mediahide")))
        assertEquals(2, DocPager.countDocMatches(d, "MEDIAHIDE"))
        assertEquals(0, DocPager.countDocMatches(d, "   "))
    }
}