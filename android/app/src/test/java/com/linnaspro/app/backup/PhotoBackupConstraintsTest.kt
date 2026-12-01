package com.linnaspro.app.backup

import androidx.work.Constraints
import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AND-P-02:相册自动备份的 WorkManager 约束。
 *
 * 备份会把相册持续上传数小时,原来只限制网络类型;这里锁定「电量低时推迟」这一条,
 * 防止后续改动把这行删掉。
 *
 * 注意:`androidx.work.Constraints` 把 `requiresBatteryNotLow` 声明为 private 且不提供 getter,
 * 所以用反射读取;网络类型有公开 getter,直接断言。
 */
class PhotoBackupConstraintsTest {

    @Test
    fun wifiOnlyUsesUnmeteredNetwork() {
        assertEquals(NetworkType.UNMETERED, PhotoBackupScheduler.constraintsFor(wifiOnly = true).requiredNetworkType)
    }

    @Test
    fun anyNetworkUsesConnected() {
        assertEquals(NetworkType.CONNECTED, PhotoBackupScheduler.constraintsFor(wifiOnly = false).requiredNetworkType)
    }

    @Test
    fun batteryNotLowIsRequired() {
        assertTrue(requiresBatteryNotLow(PhotoBackupScheduler.constraintsFor(wifiOnly = true)))
        assertTrue(requiresBatteryNotLow(PhotoBackupScheduler.constraintsFor(wifiOnly = false)))
    }

    @Test
    fun chargingIsNotRequired() {
        // 备份不需要插电:要求充电会让大部分时间的备份被推迟,与「随时可备份」的产品预期冲突
        assertEquals(false, readPrivateBoolean(PhotoBackupScheduler.constraintsFor(wifiOnly = false), "requiresCharging"))
    }

    private fun requiresBatteryNotLow(c: Constraints): Boolean =
        readPrivateBoolean(c, "requiresBatteryNotLow")

    /** Constraints 的电池类约束没有公开 getter,只能读字段。 */
    private fun readPrivateBoolean(c: Constraints, field: String): Boolean {
        val f = Constraints::class.java.getDeclaredField(field)
        f.isAccessible = true
        return f.getBoolean(c)
    }
}