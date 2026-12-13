package com.linnaspro.app.space

import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.ui.space.bulkSelectedSeqs
import com.linnaspro.app.ui.space.bulkZipFileName
import com.linnaspro.app.ui.space.deviceMemberKey
import com.linnaspro.app.ui.space.parseDeviceMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 新建会话设备成员键 / 多选 seq 收集 / zip 文件名 的纯逻辑单测。 */
class SpaceBulkOpsExtTest {

    private fun msg(seq: Long): SpaceMessage =
        SpaceMessage(seq = seq, kind = "text", text = "", sender = "", clientId = "", created = 0L)

    @Test
    fun deviceMemberKey_embedsAccountAndDevice() {
        assertEquals("dev:id:u1:9f0c1779bfe645a0", deviceMemberKey("id:u1", "9f0c1779bfe645a0"))
        // 无冒号的简单账号也成立。
        assertEquals("dev:alice:d1", deviceMemberKey("alice", "d1"))
    }

    @Test
    fun parseDeviceMember_roundTripsAccountWithColons() {
        val member = deviceMemberKey("id:u1", "9f0c1779bfe645a0")
        val parsed = parseDeviceMember(member)
        assertEquals("id:u1" to "9f0c1779bfe645a0", parsed)
    }

    @Test
    fun parseDeviceMember_rejectsNonDeviceAndMalformed() {
        assertNull(parseDeviceMember("id:u1"))       // 账号本身
        assertNull(parseDeviceMember("dev:abc"))     // 缺少设备 id 前的分隔冒号
        assertNull(parseDeviceMember("dev:id:u1:"))  // 设备 id 为空
        assertNull(parseDeviceMember(""))
    }

    @Test
    fun bulkSelectedSeqs_keepsOnlySelectedSortedDistinct() {
        val messages = listOf(msg(3), msg(1), msg(2), msg(10))
        val seqs = bulkSelectedSeqs(messages, setOf(10L, 3L, 2L, 99L))
        assertEquals(listOf(2L, 3L, 10L), seqs)
    }

    @Test
    fun bulkSelectedSeqs_emptyWhenNothingSelected() {
        assertTrue(bulkSelectedSeqs(listOf(msg(1), msg(2)), emptySet()).isEmpty())
    }

    @Test
    fun bulkZipFileName_sanitizesAndCarriesCountAndStamp() {
        val name = bulkZipFileName("会话:测试/1", 3, 0L)
        assertTrue(name.startsWith("LinNasPro-"))
        assertTrue(name.endsWith(".zip"))
        // 非法字符（: / 等）被替换为下划线，文件名里不再出现路径分隔符或冒号。
        assertFalse(name.contains('/'))
        assertFalse(name.contains(':'))
        assertTrue(Regex("^LinNasPro-.*-3-\\d{8}-\\d{6}\\.zip$").matches(name))
    }

    @Test
    fun bulkZipFileName_fallsBackWhenLabelBlank() {
        assertTrue(bulkZipFileName("   ", 0, 0L).contains("space-attachments"))
    }
}
