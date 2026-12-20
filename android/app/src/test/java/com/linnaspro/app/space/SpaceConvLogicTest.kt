package com.linnaspro.app.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.ui.space.BulkOutcome
import com.linnaspro.app.ui.space.BulkProgress
import com.linnaspro.app.ui.space.NewConvError
import com.linnaspro.app.ui.space.NewConvKind
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceConversationLast
import com.linnaspro.app.ui.space.SpaceConversationMember
import com.linnaspro.app.ui.space.SpacePeer
import com.linnaspro.app.ui.space.SpacePeerDevice
import com.linnaspro.app.ui.space.bulkPlan
import com.linnaspro.app.ui.space.bulkProgress
import com.linnaspro.app.ui.space.conversationSubtitle
import com.linnaspro.app.ui.space.conversationTitle
import com.linnaspro.app.ui.space.conversationUnreadTotal
import com.linnaspro.app.ui.space.filterConversations
import com.linnaspro.app.ui.space.groupConversations
import com.linnaspro.app.ui.space.newConversationMembers
import com.linnaspro.app.ui.space.nextBulkProgress
import com.linnaspro.app.ui.space.peerDeviceSummary
import com.linnaspro.app.ui.space.pickDefaultConv
import com.linnaspro.app.ui.space.recordOutcome
import com.linnaspro.app.ui.space.sortConversations
import com.linnaspro.app.ui.space.unreadBadge
import com.linnaspro.app.ui.space.validateNewConversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 会话列表 / 新建校验 / 批量下载队列等纯逻辑的 JVM 单测。 */
class SpaceConvLogicTest {

    private fun member(key: String, name: String, me: Boolean = false) =
        SpaceConversationMember(key = key, name = name, isMe = me)

    private fun conv(
        id: String,
        kind: String,
        title: String = "",
        updated: String = "",
        unread: Int = 0,
        members: List<SpaceConversationMember> = emptyList(),
        lastText: String = "",
    ) = SpaceConversation(
        id = id,
        kind = kind,
        title = title,
        members = members,
        last = if (lastText.isEmpty()) null else SpaceConversationLast(
            seq = 1, text = lastText, kind = "text", created = 0, sender = "x",
        ),
        unread = unread,
        updated = updated,
        owner = false,
    )

    @Test
    fun sortPutsSelfFirstThenByUpdatedDescending() {
        val self = conv("self:me", SpaceConversation.SELF, updated = "2026-01-01T00:00:00Z")
        val older = conv("direct:a", SpaceConversation.DIRECT, updated = "2026-02-01T09:00:00Z")
        val newer = conv("direct:b", SpaceConversation.DIRECT, updated = "2026-03-01T09:00:00Z")
        val noTime = conv("direct:c", SpaceConversation.DIRECT, updated = "")
        val sorted = sortConversations(listOf(older, newer, noTime, self))
        assertEquals(listOf("self:me", "direct:b", "direct:a", "direct:c"), sorted.map { it.id })
    }

    @Test
    fun unreadTotalAndBadge() {
        val list = listOf(conv("a", SpaceConversation.DIRECT, unread = 3), conv("b", SpaceConversation.GROUP, unread = 5))
        assertEquals(8, conversationUnreadTotal(list))
        assertEquals("", unreadBadge(0))
        assertEquals("7", unreadBadge(7))
        assertEquals("99+", unreadBadge(120))
    }

    @Test
    fun conversationTitlePriority() {
        val selfLabel = "我的设备"
        // 服务端标题优先
        assertEquals("项目群", conversationTitle(conv("g", SpaceConversation.GROUP, title = "项目群"), selfLabel))
        // 自会话回落
        assertEquals(selfLabel, conversationTitle(conv("s", SpaceConversation.SELF), selfLabel))
        // 单聊用对端名字
        assertEquals(
            "李雷",
            conversationTitle(
                conv("d", SpaceConversation.DIRECT, members = listOf(member("me", "我", me = true), member("li", "李雷"))),
                selfLabel,
            ),
        )
        // 群聊拼接其余成员
        assertEquals(
            "李雷、韩梅梅",
            conversationTitle(
                conv(
                    "g2", SpaceConversation.GROUP,
                    members = listOf(member("me", "我", me = true), member("li", "李雷"), member("han", "韩梅梅")),
                ),
                selfLabel,
            ),
        )
    }

    @Test
    fun conversationSubtitleIsLastText() {
        assertEquals("", conversationSubtitle(conv("d", SpaceConversation.DIRECT)))
        assertEquals("晚上见", conversationSubtitle(conv("d", SpaceConversation.DIRECT, lastText = "晚上见")))
    }

    @Test
    fun validateNewConversationRules() {
        assertNull(validateNewConversation(NewConvKind.Direct, 1))
        assertEquals(NewConvError.NeedExactlyOne, validateNewConversation(NewConvKind.Direct, 2))
        assertEquals(NewConvError.NeedExactlyOne, validateNewConversation(NewConvKind.Direct, 0))
        assertNull(validateNewConversation(NewConvKind.Group, 2))
        assertNull(validateNewConversation(NewConvKind.Group, 5))
        assertEquals(NewConvError.NeedAtLeastTwo, validateNewConversation(NewConvKind.Group, 1))
    }

    @Test
    fun newConversationMembersTrimsDedupesAndDropsBlank() {
        val members = newConversationMembers(listOf(" a ", "", "a", "b", "  ", "b", "c"))
        assertEquals(listOf("a", "b", "c"), members)
    }

    @Test
    fun peerDeviceSummaryJoinsDeviceNames() {
        val peer = SpacePeer(
            key = "li",
            name = "李雷",
            self = false,
            devices = listOf(
                SpacePeerDevice("d1", "手机", "android", ""),
                SpacePeerDevice("d2", "", "windows", ""),
            ),
        )
        assertEquals("手机 · windows", peerDeviceSummary(peer))
    }

    private fun att(id: String, name: String = "f-$id") =
        SpaceAttachment(id = id, name = name, size = 1, mime = "application/octet-stream", created = 0)

    private fun msg(seq: Long, vararg ids: String) = SpaceMessage(
        seq = seq,
        kind = "file",
        text = "",
        sender = "a",
        clientId = "c$seq",
        created = 0,
        attachments = ids.map { att(it) },
    )

    @Test
    fun bulkPlanOrdersBySeqFlattensAndDedupes() {
        val plan = bulkPlan(
            listOf(
                msg(3, "c"),
                msg(1, "a", "b"),
                msg(2, "b"), // 重复 b 应跳过
                msg(4, ""), // 空 id 跳过
            ),
        )
        assertEquals(listOf("a", "b", "c"), plan.items.map { it.id })
        assertEquals(3, plan.total)
        assertFalse(plan.isEmpty)
        assertTrue(bulkPlan(emptyList()).isEmpty)
    }

    @Test
    fun bulkOutcomeAccumulatesAndTracksFailures() {
        var o = BulkOutcome(0, 0)
        o = recordOutcome(o, true)
        o = recordOutcome(o, false)
        o = recordOutcome(o, true)
        assertEquals(2, o.success)
        assertEquals(1, o.failed)
        assertEquals(3, o.total)
        assertFalse(o.allSucceeded)
        assertTrue(recordOutcome(BulkOutcome(0, 0), true).allSucceeded)
    }

    @Test
    fun bulkProgressFractionAndIndex() {
        assertEquals(0f, bulkProgress(0, 4).fraction, 0.0001f)
        assertEquals(0.5f, bulkProgress(2, 4).fraction, 0.0001f)
        assertEquals(1f, bulkProgress(0, 0).fraction, 0.0001f)
        assertEquals(1, bulkProgress(0, 4).index)
        assertEquals(4, bulkProgress(3, 4).index)
        val next = nextBulkProgress(bulkProgress(0, 2))
        assertEquals(1, next.done)
        assertEquals(2, nextBulkProgress(bulkProgress(1, 2)).done)
    }

    @Test
    fun pickDefaultConvPrefersMostRecentlyUpdated() {
        val self = conv("self:me", SpaceConversation.SELF, updated = "2026-01-01T00:00:00Z")
        val group = conv("g1", SpaceConversation.GROUP, updated = "2026-12-19T12:00:00Z")
        val direct = conv("d1", SpaceConversation.DIRECT, updated = "2026-06-01T00:00:00Z")
        assertEquals("g1", pickDefaultConv(listOf(self, group, direct))?.id)
        assertNull(pickDefaultConv(emptyList()))
    }

    @Test
    fun pickDefaultConvFallsBackToLastCreated() {
        val a = conv("a", SpaceConversation.GROUP, updated = "2026-12-19T12:00:00Z").copy(
            last = SpaceConversationLast(1, "", "text", 100, "x"),
        )
        val b = conv("b", SpaceConversation.GROUP, updated = "2026-12-19T12:00:00Z").copy(
            last = SpaceConversationLast(2, "", "text", 200, "x"),
        )
        assertEquals("b", pickDefaultConv(listOf(a, b))?.id)
    }

    @Test
    fun filterConversationsMatchesTitleSubtitleAndMembersIgnoringCase() {
        val self = conv("self:me", SpaceConversation.SELF, title = "我的设备", updated = "2026-12-19T12:00:00Z")
        val direct = conv(
            "direct:a", SpaceConversation.DIRECT, updated = "2026-12-19T13:00:00Z",
            members = listOf(member("u1", "Alice"), member("u2", "Bob")),
        )
        val group = conv("group:1", SpaceConversation.GROUP, title = "项目群", updated = "2026-12-19T11:00:00Z")
        val all = listOf(self, direct, group)
        assertEquals(all, filterConversations(all, "  ", "我的设备"))
        assertEquals(listOf("direct:a"), filterConversations(all, "ALICE", "我的设备").map { it.id })
        assertEquals(listOf("group:1"), filterConversations(all, "项目", "我的设备").map { it.id })
        assertTrue(filterConversations(all, "不存在", "我的设备").isEmpty())
    }

    @Test
    fun groupConversationsOrdersSelfDirectGroupAndSortsByRecent() {
        val self = conv("self:me", SpaceConversation.SELF, updated = "2026-01-01T00:00:00Z")
        val directOld = conv("direct:a", SpaceConversation.DIRECT, updated = "2026-02-01T09:00:00Z")
        val directNew = conv("direct:b", SpaceConversation.DIRECT, updated = "2026-03-01T09:00:00Z")
        val group = conv("group:1", SpaceConversation.GROUP, updated = "2026-02-15T09:00:00Z")
        val groups = groupConversations(listOf(directOld, group, directNew, self))
        assertEquals(listOf(SpaceConversation.SELF, SpaceConversation.DIRECT, SpaceConversation.GROUP), groups.map { it.kind })
        assertEquals(listOf("direct:b", "direct:a"), groups[1].items.map { it.id })
        // 空组不返回
        val onlySelf = groupConversations(listOf(self))
        assertEquals(listOf(SpaceConversation.SELF), onlySelf.map { it.kind })
    }
}
