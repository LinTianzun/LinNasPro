package com.linnaspro.app.backup

import org.junit.Assert.assertEquals
import org.junit.Test

/** 设备名口径:设备管理别名 > 本地历史命名 > 机型名。 */
class BackupDeviceNameTest {
    @Test
    fun aliasWins() = assertEquals("客厅手机", BackupConfig.resolveDeviceName(" 客厅手机 ", "旧名", "Pixel"))

    @Test
    fun aliasBlankFallsBackToLocal() = assertEquals("旧名", BackupConfig.resolveDeviceName("", "旧名", "Pixel"))

    @Test
    fun bothBlankFallsBackToModel() = assertEquals("Pixel", BackupConfig.resolveDeviceName(null, null, "Pixel"))

    @Test
    fun serverDeviceIdMatchesGoAlgorithm() =
        assertEquals("363bd301d8dd", BackupConfig.expectedServerDeviceId("0123456789abcdef"))

    @Test
    fun serverDeviceIdIgnoresSurroundingSpaces() =
        assertEquals(
            BackupConfig.expectedServerDeviceId("0123456789abcdef"),
            BackupConfig.expectedServerDeviceId("  0123456789abcdef  "),
        )

    @Test
    fun allBlankIsAndroid() = assertEquals("Android", BackupConfig.resolveDeviceName("", "  ", "  "))
}
