package com.linnaspro.app.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.SpaceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceNotifyLogicTest {

    private fun status(latest: Long, unread: Long): SpaceStatus = SpaceStatus(
        latest = latest,
        readSeq = latest - unread,
        unread = unread,
        messageCount = 0,
        attachmentBytes = 0,
        quotaBytes = 0,
        maxFileBytes = 0,
        retentionDays = 0,
    )

    private fun message(
        seq: Long,
        deviceId: String = "pc",
        sender: String = "alice",
        text: String = "hello",
        deviceName: String = "客厅电脑",
        attachments: List<SpaceAttachment> = emptyList(),
    ): SpaceMessage = SpaceMessage(
        seq = seq,
        kind = "text",
        text = text,
        sender = sender,
        clientId = "",
        deviceId = deviceId,
        deviceName = deviceName,
        platform = "PC",
        created = 0,
        attachments = attachments,
    )

    @Test
    fun fetchOnlyWhenUnreadAndNewerThanCursor() {
        assertTrue(shouldFetchSpaceNotify(status(latest = 10, unread = 2), notifiedCursor = 8))
        assertFalse(shouldFetchSpaceNotify(status(latest = 10, unread = 0), notifiedCursor = 8))
        assertFalse(shouldFetchSpaceNotify(status(latest = 8, unread = 2), notifiedCursor = 8))
    }

    @Test
    fun filtersMessagesSentByThisDevice() {
        val rows = listOf(
            message(1, deviceId = "pc"),
            message(2, deviceId = "phone"),
            message(3, deviceId = ""),
        )
        assertEquals(listOf(1L, 3L), incomingSpaceMessages(rows, "phone").map { it.seq })
        assertEquals(3, incomingSpaceMessages(rows, "").size)
    }

    @Test
    fun titleAndBodyUseLatestMessage() {
        assertEquals("对话空间 · 2 条新消息", spaceNotifyTitle(2))
        assertEquals("alice：hello", spaceNotifyBody(message(5)))
        assertEquals(
            "客厅电脑：[附件]",
            spaceNotifyBody(message(5, sender = "", text = "")),
        )
        val withAttachment = message(
            6,
            sender = "",
            text = "",
            attachments = listOf(SpaceAttachment("a1", "报告.pdf", 10, "application/pdf", 0)),
        )
        assertEquals("客厅电脑：报告.pdf", spaceNotifyBody(withAttachment))
    }

    @Test
    fun cursorAlwaysAdvancesToServerLatest() {
        val ownOnly = listOf(message(9, deviceId = "phone"))
        assertEquals(12L, nextSpaceNotifyCursor(8L, status(latest = 12, unread = 3), ownOnly))
        assertEquals(12L, nextSpaceNotifyCursor(8L, status(latest = 12, unread = 3), emptyList()))
        assertEquals(8L, nextSpaceNotifyCursor(8L, status(latest = 0, unread = 0), emptyList()))
    }

    @Test
    fun accountBindingResetsOnlyOnRealAccountSwitch() {
        assertFalse(spaceNotifyNeedsReset("", "http://nas|alice"))
        assertFalse(spaceNotifyNeedsReset("http://nas|alice", spaceNotifyAccountKey("HTTP://NAS/", "Alice")))
        assertTrue(spaceNotifyNeedsReset("http://nas|alice", "http://nas|bob"))
    }
}
