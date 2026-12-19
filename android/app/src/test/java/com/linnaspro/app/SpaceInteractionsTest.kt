package com.linnaspro.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 交互态字段(收藏/置顶/撤回/表情)的解析与序列化回归。 */
@RunWith(RobolectricTestRunner::class)
class SpaceInteractionsTest {
    @Test
    fun parseMessageInteractionFields() {
        val reactions = JSONArray().put(
            JSONObject().put("emoji", "👍").put("devices", JSONArray().put("dev-a").put("dev-b")),
        )
        val o = JSONObject()
            .put("seq", 7)
            .put("kind", "text")
            .put("text", "hi")
            .put("sender", "alice")
            .put("created", 123L)
            .put("starred", true)
            .put("pinned", false)
            .put("recalled", true)
            .put("reactions", reactions)

        val m = o.toSpaceMessage()
        assertTrue(m.starred)
        assertFalse(m.pinned)
        assertTrue(m.recalled)
        assertEquals(1, m.reactions.size)
        assertEquals("👍", m.reactions[0].emoji)
        assertEquals(listOf("dev-a", "dev-b"), m.reactions[0].devices)
    }

    @Test
    fun messageWithoutInteractionFieldsDefaultsFalse() {
        val o = JSONObject()
            .put("seq", 1)
            .put("kind", "text")
            .put("text", "x")
            .put("sender", "a")
            .put("created", 1L)
        val m = o.toSpaceMessage()
        assertFalse(m.starred)
        assertFalse(m.pinned)
        assertFalse(m.recalled)
        assertTrue(m.reactions.isEmpty())
    }

    @Test
    fun parseConversationPinned() {
        val o = JSONObject()
            .put("id", "self:alice")
            .put("kind", "self")
            .put("title", "")
            .put("unread", 1)
            .put("pinned", true)
        assertTrue(o.toSpaceConversation().pinned)
    }
}
