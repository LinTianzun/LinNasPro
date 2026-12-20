package com.linnaspro.app.ui.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacePrototypeLogicTest {

    private fun msg(
        seq: Long,
        text: String = "",
        replyTo: Long = 0,
        starred: Boolean = false,
        attachments: List<SpaceAttachment> = emptyList(),
    ) = SpaceMessage(
        seq = seq,
        kind = "text",
        text = text,
        sender = "linlin",
        clientId = "",
        created = seq,
        replyTo = replyTo,
        replyText = "",
        starred = starred,
        attachments = attachments,
    )

    @Test
    fun sensitiveDraftCoversPasswordsTokensAndIds() {
        assertTrue(isSensitiveDraft("password=123456"))
        assertTrue(isSensitiveDraft("我的身份证 440301199001011234"))
        assertTrue(isSensitiveDraft("sk-abcdefgh123456"))
        assertFalse(isSensitiveDraft("周末一起去看照片"))
    }

    @Test
    fun firstUrlTrimsChinesePunctuation() {
        assertEquals("https://example.com/a", spaceFirstUrl("给你 https://example.com/a。"))
        assertEquals("http://nas.local/s/1", spaceFirstUrl("http://nas.local/s/1，自取"))
        assertNull(spaceFirstUrl("没有链接"))
    }

    @Test
    fun searchFiltersHonorShapeAndStar() {
        val image = msg(1, "[图片]", attachments = listOf(SpaceAttachment("a", "screen.png", 1, "image/png", 1)))
        val link = msg(2, "看这里 https://example.com/x")
        val plain = msg(3, "普通文本")
        val star = msg(4, "收藏内容", starred = true)

        assertTrue(spaceSearchMatch(image, "", SpaceSearchFilter.IMAGE))
        assertFalse(spaceSearchMatch(plain, "", SpaceSearchFilter.IMAGE))
        assertTrue(spaceSearchMatch(link, "", SpaceSearchFilter.LINK))
        assertFalse(spaceSearchMatch(plain, "", SpaceSearchFilter.LINK))
        assertTrue(spaceSearchMatch(plain, "", SpaceSearchFilter.TEXT))
        assertFalse(spaceSearchMatch(link, "", SpaceSearchFilter.TEXT))
        assertTrue(spaceSearchMatch(star, "", SpaceSearchFilter.STARRED))
        assertFalse(spaceSearchMatch(plain, "", SpaceSearchFilter.STARRED))
        assertTrue(spaceSearchMatch(image, "screen", SpaceSearchFilter.ALL))
        assertFalse(spaceSearchMatch(image, "missing", SpaceSearchFilter.ALL))
    }

    @Test
    fun mentionParseAndApply() {
        assertEquals("lin", spaceMentionQuery("hi @lin"))
        assertNull(spaceMentionQuery("hi lin"))
        assertEquals(
            listOf("所有人", "妈妈", "爸爸"),
            spaceMentionCandidates(" ", listOf("妈妈", "爸爸"), listOf("妈妈")),
        )
        assertEquals("hi @妈妈 ", spaceApplyMention("hi @妈", "妈妈"))
    }

    @Test
    fun threadCollectsAncestorsAndReplies() {
        val messages = listOf(
            msg(1, "根消息"),
            msg(2, "回复根", replyTo = 1),
            msg(3, "回复二级", replyTo = 2),
            msg(4, "无关消息"),
        )
        assertEquals(listOf(1L, 2L, 3L), spaceThreadMessages(messages, 2).map { it.seq })
        assertTrue(spaceThreadMessages(messages, 999).isEmpty())
    }

    @Test
    fun quoteForestBuildsNestedTreeAndAncestors() {
        val messages = listOf(
            msg(1, "根消息"),
            msg(2, "回复根", replyTo = 1),
            msg(3, "回复二级", replyTo = 2),
            msg(4, "无关消息"),
            msg(5, "孤儿回复", replyTo = 999),
        )
        val forest = buildSpaceQuoteForest(messages)
        assertEquals(listOf(1L, 4L, 5L), forest.map { it.seq })
        assertEquals(listOf(2L), forest[0].children.map { it.seq })
        assertEquals(listOf(3L), forest[0].children[0].children.map { it.seq })
        assertEquals(2, forest[0].children[0].children[0].depth)
        assertEquals(setOf(1L, 2L), spaceQuoteAncestors(messages, 3))
        assertTrue(spaceQuoteAncestors(messages, 1).isEmpty())
    }

    @Test
    fun quoteForestBreaksCyclesWithoutLosingMessages() {
        val messages = listOf(
            msg(1, "A", replyTo = 2),
            msg(2, "B", replyTo = 1),
        )
        val forest = buildSpaceQuoteForest(messages)
        assertEquals(1, forest.size)
        assertEquals(1L, forest[0].seq)
        assertEquals(listOf(2L), forest[0].children.map { it.seq })
    }

    @Test
    fun conversationTimeLabelUsesPrototypeFormat() {
        assertEquals("13:36", spaceConvTimeLabel("2026-12-11T13:36:00Z"))
        assertEquals("12-11", spaceConvTimeLabel("2026-12-11"))
        assertEquals("", spaceConvTimeLabel(""))
    }

    @Test
    fun onlineCountHandlesSelfAndDeviceMembers() {
        val self = SpaceConversation(
            id = "self:u1",
            kind = SpaceConversation.SELF,
            title = "",
        )
        val peers = listOf(
            SpacePeer(
                key = "u1",
                name = "我",
                self = true,
                devices = listOf(
                    SpacePeerDevice("d1", "Android", "android", "", true),
                    SpacePeerDevice("d2", "PC", "windows", "", false),
                ),
            ),
            SpacePeer(
                key = "u2",
                name = "妈妈",
                self = false,
                devices = listOf(SpacePeerDevice("d3", "iPhone", "ios", "", true)),
            ),
        )
        assertEquals(1, conversationOnlineCount(self, peers))

        val direct = SpaceConversation(
            id = "direct:u1|u2",
            kind = SpaceConversation.DIRECT,
            title = "",
            members = listOf(
                SpaceConversationMember("u1", "我", true),
                SpaceConversationMember("u2", "妈妈", false),
            ),
        )
        assertEquals(2, conversationOnlineCount(direct, peers))
    }
}
