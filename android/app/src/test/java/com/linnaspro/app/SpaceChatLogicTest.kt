package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceChatLogicTest {
    @Test
    fun replySnippetCollapsesWhitespaceAndFallsBackForAttachments() {
        assertEquals("你好 世界", spaceReplySnippet(" 你好\n\n\t世界 "))
        assertEquals("[附件]", spaceReplySnippet("   "))
        assertEquals("012345678…", spaceReplySnippet("0123456789abcdef", limit = 10))
    }

    @Test
    fun replySenderLabelPrefersSnapshotThenOwnership() {
        assertEquals("alice", spaceReplySenderLabel("alice", originalMine = false))
        assertEquals("我", spaceReplySenderLabel("", originalMine = true))
        assertEquals("原消息", spaceReplySenderLabel("", originalMine = false))
        assertEquals("对方", spaceReplySenderLabel("", originalMine = null, fallback = "对方"))
    }

    @Test
    fun joinCopiedTextSkipsBlankAndSeparatesWithBlankLine() {
        assertEquals("第一行\n\n第二行", spaceJoinCopiedText(listOf(" 第一行 ", "", "  ", "第二行")))
        assertEquals("", spaceJoinCopiedText(listOf(" ", "")))
    }

    @Test
    fun searchSnippetKeepsHitAndAddsEllipsis() {
        val text = "0123456789abcdefghijKEYWORDklmnopqrstuvwxyz"
        val snippet = spaceSearchSnippet(text, "keyword", limit = 20)
        assertTrue(snippet.contains("KEYWORD"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.length <= 22)
    }

    @Test
    fun searchSnippetWithoutHitTruncatesHead() {
        val snippet = spaceSearchSnippet("0123456789abcdefghijklmnopqrstuvwxyz", "zzz", limit = 10)
        assertEquals("012345678…", snippet)
        assertEquals("[附件]", spaceSearchSnippet("", "zzz"))
    }
}
