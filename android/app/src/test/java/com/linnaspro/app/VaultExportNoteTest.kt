package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 保险箱导出进度副文案与重试策略的纯逻辑测试。 */
class VaultExportNoteTest {

    @Test
    fun `speed formatting scales units`() {
        assertEquals("", formatVaultSpeed(0))
        assertEquals("512 B/s", formatVaultSpeed(512))
        assertEquals("1.5 KB/s", formatVaultSpeed(1536))
        assertEquals("12.5 MB/s", formatVaultSpeed(13107200))
    }

    @Test
    fun `eta formatting uses m ss and h mm ss`() {
        assertEquals("", formatVaultEta(0))
        assertEquals("0:45", formatVaultEta(45))
        assertEquals("1:20", formatVaultEta(80))
        assertEquals("1:00:05", formatVaultEta(3605))
    }

    @Test
    fun `info combines queue position speed and eta`() {
        val pending = VaultTempJob(id = "a", state = "pending", queuePosition = 2)
        val p = vaultExportInfo(pending)
        assertEquals(2, p.queuePosition)
        assertEquals("", p.speed)
        assertEquals("", p.eta)
        val running = VaultTempJob(
            id = "b",
            state = "running",
            percent = 40,
            speedBps = 10L * 1024 * 1024,
            etaSeconds = 80,
        )
        val r = vaultExportInfo(running)
        assertEquals(0, r.queuePosition)
        assertEquals("10.0 MB/s", r.speed)
        assertEquals("1:20", r.eta)
        val empty = vaultExportInfo(VaultTempJob(id = "c", state = "running"))
        assertEquals(VaultExportInfo(), empty)
        // 排队位次只在 pending 生效,进入 running 后不再显示。
        assertEquals(0, vaultExportInfo(running.copy(queuePosition = 3)).queuePosition)
    }

    @Test
    fun `only explicit failed state is retried`() {
        assertTrue(shouldRetryVaultExport("failed"))
        assertFalse(shouldRetryVaultExport("cancelled"))
        assertFalse(shouldRetryVaultExport("done"))
        assertFalse(shouldRetryVaultExport("pending"))
    }
}