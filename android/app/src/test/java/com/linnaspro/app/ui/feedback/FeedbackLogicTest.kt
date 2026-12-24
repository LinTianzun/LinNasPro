package com.linnaspro.app.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackLogicTest {

    @Test
    fun acceptsValidDraftForEveryCategory() {
        for (c in FeedbackCategory.entries) {
            assertNull(
                c.wire,
                FeedbackRules.validationOf(c.wire, "标题够长", "这里有足够长的描述内容", ""),
            )
        }
        assertNull(FeedbackRules.validationOf("bug", "a b", "描述".repeat(5), "@tester"))
    }

    @Test
    fun rejectsBadCategoryAndLengths() {
        assertEquals(FeedbackValidation.Category, FeedbackRules.validationOf("ios", "标题够长", "这里有足够长的描述内容", ""))
        assertEquals(FeedbackValidation.TitleShort, FeedbackRules.validationOf("bug", " a ", "这里有足够长的描述内容", ""))
        assertEquals(
            FeedbackValidation.TitleLong,
            FeedbackRules.validationOf("bug", "题".repeat(FeedbackRules.TITLE_MAX + 1), "这里有足够长的描述内容", ""),
        )
        assertEquals(FeedbackValidation.ContentShort, FeedbackRules.validationOf("bug", "标题够长", "太短了", ""))
        assertEquals(
            FeedbackValidation.ContentLong,
            FeedbackRules.validationOf("bug", "标题够长", "长".repeat(FeedbackRules.CONTENT_MAX + 1), ""),
        )
        assertEquals(
            FeedbackValidation.ContactLong,
            FeedbackRules.validationOf("bug", "标题够长", "这里有足够长的描述内容", "x".repeat(FeedbackRules.CONTACT_MAX + 1)),
        )
    }

    @Test
    fun collapsesTitleToSingleLineLikeServer() {
        assertEquals("播放器 控制条 遮挡字幕", FeedbackRules.singleLine("  播放器\r\n控制条\t遮挡字幕  "))
    }

    @Test
    fun truncatesByCodePointNotSurrogateHalf() {
        val emoji = "😀😀😀"
        val cut = FeedbackRules.truncate(emoji, 2)
        assertEquals("😀😀", cut)
        assertEquals(2, FeedbackRules.charCount(cut))
    }

    @Test
    fun diagnosticsContainVersionDeviceAndStayBounded() {
        val text = FeedbackRules.diagnostics("2.4.151", "14", "Xiaomi", "23127PN0CC", "zh-CN")
        assertTrue(text.contains("Android app 2.4.151"))
        assertTrue(text.contains("Device: Xiaomi 23127PN0CC"))
        assertTrue(text.contains("OS: Android 14"))
        assertTrue(text.contains("Locale: zh-CN"))
        assertTrue(FeedbackRules.charCount(text) <= FeedbackRules.DIAGNOSTICS_MAX)
    }
}