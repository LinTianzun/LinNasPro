package com.linnaspro.app.ui.version

import com.linnaspro.app.UpdateCheckWorker
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 更新包断点续传决策与后台检查设置纯逻辑单测。 */
class UpdateDownloaderTest {

    @Test
    fun planResumeAppendsOn206RestartsOn200AndFreshWhenNoPart() {
        assertEquals(ResumePlan.FRESH, planResume(0, 206))
        assertEquals(ResumePlan.FRESH, planResume(0, 200))
        assertEquals(ResumePlan.APPEND, planResume(1024, 206))
        assertEquals(ResumePlan.RESTART, planResume(1024, 200))
        // 服务端返回其它状态时从头处理。
        assertEquals(ResumePlan.FRESH, planResume(1024, 500))
    }

    @Test
    fun parseContentRangeTotalHandlesValidInvalidAndWildcard() {
        assertEquals(1000L, parseContentRangeTotal("bytes 100-199/1000"))
        assertEquals(8_674_098L, parseContentRangeTotal("bytes 1024-8674097/8674098"))
        assertEquals(0L, parseContentRangeTotal("bytes 100-199/*"))
        assertEquals(0L, parseContentRangeTotal("bytes 100-199"))
        assertEquals(0L, parseContentRangeTotal(null))
        assertEquals(0L, parseContentRangeTotal(""))
        assertEquals(0L, parseContentRangeTotal("bytes 0-0/0"))
    }

    @Test
    fun resumeBytesReadsExistingPartOnly() {
        val dir = Files.createTempDirectory("upd-resume").toFile()
        val part = File(dir, "a.apk.part")
        assertEquals(0L, resumeBytes(part))
        part.writeBytes(ByteArray(17))
        assertEquals(17L, resumeBytes(part))
        val empty = File(dir, "empty.apk.part")
        empty.writeBytes(ByteArray(0))
        assertEquals(0L, resumeBytes(empty))
    }

    @Test
    fun updateApkFileNameIsVersionScopedAndSanitized() {
        val dir = File("/tmp/update")
        val ver = ServerVer(code = 368, name = "2.4.157 beta/1", url = "", notes = "")
        val f = updateApkFile(dir, ver)
        assertEquals("linnaspro-update-368-2.4.157_beta_1.apk", f.name)
        assertEquals("a.apk.part", partFileFor(File(dir, "a.apk")).name)
    }

    @Test
    fun normalizeUpdateIntervalOnlyAcceptsPresetHours() {
        assertEquals(6, normalizeUpdateInterval(6))
        assertEquals(12, normalizeUpdateInterval(12))
        assertEquals(24, normalizeUpdateInterval(24))
        assertEquals(72, normalizeUpdateInterval(72))
        assertEquals(12, normalizeUpdateInterval(0))
        assertEquals(12, normalizeUpdateInterval(5))
        assertEquals(12, normalizeUpdateInterval(-1))
    }

    @Test
    fun normalizeConfigClampsIntervalAndPreservesSwitches() {
        val raw = UpdateCheckConfig(enabled = false, intervalHours = 999, wifiOnly = true, notify = false)
        val c = normalizeUpdateConfig(raw)
        assertEquals(12, c.intervalHours)
        assertFalse(c.enabled)
        assertTrue(c.wifiOnly)
        assertFalse(c.notify)
    }

    @Test
    fun rescheduleOnlyWhenScheduleAffectingSettingsChange() {
        val base = UpdateCheckConfig()
        assertFalse(UpdateCheckWorker.shouldReschedule(base, base.copy(notify = false)))
        assertTrue(UpdateCheckWorker.shouldReschedule(base, base.copy(enabled = false)))
        assertTrue(UpdateCheckWorker.shouldReschedule(base, base.copy(intervalHours = 24)))
        assertTrue(UpdateCheckWorker.shouldReschedule(base, base.copy(wifiOnly = true)))
    }
}